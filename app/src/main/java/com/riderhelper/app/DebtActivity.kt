package com.riderhelper.app

import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Debts, payments, cash spends, the bank balance you type in, and where your time went.
 * Nothing here reads your bank or your messages: you type the numbers, they stay on the phone.
 */
class DebtActivity : AppCompatActivity() {
    private lateinit var list: LinearLayout
    private var timeDays = 7
    private val cats = listOf("Food", "Bike", "Phone and data", "Home and rent", "Study and fees", "Family", "Health", "Other")

    private class TimeStats(
        val onlineMs: Long, val ridingMs: Long, val restS: Long, val custS: Long,
        val earned: Double, val net: Double, val orders: Int
    )

    private class Snap(
        val debts: List<DebtRow>, val pays: List<PayRow>, val spends: List<SpendRow>,
        val byCat: List<Pair<String, Double>>, val plan: Debt.Plan?,
        val pot: Double, val paid: Double, val trackStart: Long, val time: TimeStats
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        list = LinearLayout(this)
        list.orientation = LinearLayout.VERTICAL
        list.setPadding(dp(16), dp(8), dp(16), dp(24))
        val page = LinearLayout(this)
        page.orientation = LinearLayout.VERTICAL
        page.setBackgroundColor(col(R.color.app_bg))
        page.addView(banner("Debt", "Every debt, payment and rupee in one place"))
        page.addView(ScrollView(this).apply { addView(list) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(page)
        scrollHaptics()
    }

    override fun onResume() {
        super.onResume()
        reload()
    }

    private fun reload() {
        val app = applicationContext
        val days = timeDays
        Thread {
            val db = Db(app)
            val cfg = AppSettings(app)
            val now = System.currentTimeMillis()
            val ds = db.listDebts()
            val plan = Debt.plan(app, ds)
            val start = cfg.debtTrackStartMs
            val earned = if (start > 0L) Debt.netSince(app, start) else 0.0
            val paid = if (start > 0L) db.paymentsSum(start, now + 1) else 0.0
            val monthStart = Calendar.getInstance().apply {
                set(Calendar.DAY_OF_MONTH, 1)
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis
            val from = if (days <= 1) startOfDay() else now - days * 86_400_000L
            var online = 0L
            var riding = 0L
            for (r in db.listShifts()) {
                if (r.startMs >= from) {
                    online += (if (r.endMs > 0) r.endMs else now) - r.startMs
                    riding += r.movingMs
                }
            }
            val waits = db.orderWaitSums(from, now + 1)
            val ts = TimeStats(
                online, riding, waits[0], waits[1],
                db.earningsSum(from, now + 1), Debt.netSince(app, from), db.earningsCount(from, now + 1)
            )
            val snap = Snap(
                ds, db.recentPayments(8), db.recentSpends(6), db.spendByCategory(monthStart, now + 1),
                plan, earned, paid, start, ts
            )
            runOnUiThread { draw(snap) }
        }.start()
    }

    // ---- small helpers ----

    private fun gap(c: LinearLayout, top: Int = 12) {
        (c.layoutParams as LinearLayout.LayoutParams).topMargin = dp(top)
    }

    private fun section(text: String) {
        val t = tv(text.uppercase(Locale.ENGLISH), 12f, R.color.text_secondary, true)
        t.setPadding(dp(4), dp(18), 0, dp(2))
        list.addView(t)
    }

    private fun bar(pct: Int): ProgressBar {
        val b = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        b.max = 100
        b.progress = pct.coerceIn(0, 100)
        b.progressDrawable = ContextCompat.getDrawable(this, R.drawable.goal_progress)
        b.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(10)).apply {
            topMargin = dp(8)
            bottomMargin = dp(4)
        }
        return b
    }

    private fun btn(label: String, primary: Boolean, onClick: () -> Unit): MaterialButton {
        val b = MaterialButton(this, null, if (primary) com.google.android.material.R.attr.materialButtonStyle else com.google.android.material.R.attr.materialButtonOutlinedStyle)
        b.text = label
        b.setOnClickListener { onClick() }
        return b
    }

    private fun btnRow(vararg bs: MaterialButton): LinearLayout {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        for (b in bs) row.addView(b, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = dp(2)
            marginEnd = dp(2)
        })
        return row
    }

    private fun line(left: String, right: String, leftColor: Int = R.color.text_secondary, rightColor: Int = R.color.text_primary): LinearLayout {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.setPadding(0, dp(3), 0, dp(3))
        row.addView(tv(left, 14f, leftColor), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val r = tv(right, 14f, rightColor, true)
        r.gravity = Gravity.END
        row.addView(r)
        return row
    }

    private fun edit(hint: String, value: String, number: Boolean): EditText {
        val e = EditText(this)
        e.hint = hint
        e.setText(value)
        e.setTextColor(col(R.color.text_primary))
        e.inputType = if (number) InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL else InputType.TYPE_CLASS_TEXT
        return e
    }

    /** A dialog that stays open until [onOk] returns true, so a wrong entry does not lose what you typed. */
    private fun form(title: String, ok: String, views: List<View>, onOk: () -> Boolean) {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(20), dp(8), dp(20), 0)
        for (v in views) box.addView(v)
        val d = MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton(ok, null)
            .setNegativeButton("Cancel", null)
            .create()
        d.setOnShowListener {
            d.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener { if (onOk()) d.dismiss() }
        }
        d.show()
    }

    private fun say(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun celebrate(msg: String) {
        MaterialAlertDialogBuilder(this).setTitle("Well done").setMessage(msg).setPositiveButton("Keep going", null).show()
    }

    private fun num(e: EditText): Double? = e.text.toString().trim().toDoubleOrNull()

    private fun dateText(t: Long): String = SimpleDateFormat("d MMM", Locale.ENGLISH).format(Date(t))

    private fun hm(ms: Long): String = "${ms / 3_600_000L}h ${(ms / 60_000L) % 60}m"

    /** Runs [work] off the main thread, then shows any milestone message and redraws. */
    private fun bg(work: () -> String?) {
        val app = applicationContext
        Thread {
            val msg = try { work() } catch (e: Exception) { null }
            runOnUiThread {
                reload()
                if (msg != null) {
                    celebrate(msg)
                    Summary.post(app, 44, "Debt milestone", msg)
                }
            }
        }.start()
    }

    // ---- screen ----

    private fun draw(s: Snap) {
        list.removeAllViews()
        val t = Debt.totals(s.debts)

        // overview
        val top = card()
        gap(top)
        if (s.debts.isEmpty()) {
            top.addView(tv("No debts added yet", 18f, R.color.text_primary, true))
            top.addView(tv("Add each loan and card with its balance and yearly interest. Then log payments as you make them, and this page shows what is left, what the interest costs and when you will be free.", 13f, R.color.text_secondary))
        } else if (t.open == 0) {
            top.addView(tv("Debt-free", 24f, R.color.text_primary, true))
            top.addView(tv("Every debt you added is paid.", 13f, R.color.text_secondary))
        } else {
            top.addView(tv("DEBT LEFT", 12f, R.color.text_secondary, true))
            top.addView(tv(Debt.inr(t.remaining), 28f, R.color.text_primary, true))
            top.addView(bar(Debt.progressPct(t)))
            top.addView(line("Paid so far", Debt.inr(t.startTotal - t.remaining) + " of " + Debt.inr(t.startTotal)))
            top.addView(line("Interest costs you about", Debt.inr(t.monthlyInterest) + " a month"))
            val e = tv(Debt.etaLong(s.plan), 14f, R.color.accent_text, true)
            e.setPadding(0, dp(8), 0, 0)
            top.addView(e)
            val first = Debt.payFirst(s.debts)
            if (first != null && t.open > 1) {
                val f = tv("Pay extra on " + first.name + " first: it has the highest rate, " + trim(first.rate) + "% a year.", 13f, R.color.text_secondary)
                f.setPadding(0, dp(4), 0, 0)
                top.addView(f)
            }
        }
        list.addView(top)
        val addBtn = btn("Add a debt", true) { addDebtDialog() }
        list.addView(addBtn)

        // earnings pot
        if (s.trackStart > 0L) {
            section("Your riding money")
            val c = card()
            c.addView(line("Earned after fuel since " + dateText(s.trackStart), Debt.inr(s.pot)))
            c.addView(line("Paid to debts since then", Debt.inr(s.paid)))
            val gapAmt = s.pot - s.paid
            val msg = if (gapAmt > 0.5) Debt.inr(gapAmt) + " of what you earned is not paid to a debt yet. Log the payment when you make it."
            else "You have paid " + Debt.inr(-gapAmt) + " more than the riding earned, from other money."
            val m = tv(msg, 13f, R.color.text_secondary)
            m.setPadding(0, dp(4), 0, 0)
            c.addView(m)
            val other = AppSettings(this).debtOtherMonthly
            c.addView(line("Other money to debt each month", Debt.inr(other.toDouble())))
            c.addView(btn("Set other monthly money", false) { otherDialog() })
            val living = AppSettings(this).debtLivingMonthly
            c.addView(line("Living costs each month", Debt.inr(living.toDouble())))
            c.addView(btn("Set monthly living costs", false) { livingDialog() })
            list.addView(c)
        }

        // each debt
        if (s.debts.isNotEmpty()) section("Your debts")
        val first = Debt.payFirst(s.debts)
        for (d in s.debts) list.addView(debtCard(d, first != null && first.id == d.id && t.open > 1))

        // payments
        if (s.pays.isNotEmpty()) {
            section("Recent payments")
            val c = card()
            for (p in s.pays) {
                val r = LinearLayout(this)
                r.orientation = LinearLayout.HORIZONTAL
                r.gravity = Gravity.CENTER_VERTICAL
                val label = dateText(p.t) + "  " + p.debtName + (if (p.note.isNotBlank()) "  (" + p.note + ")" else "")
                r.addView(tv(label, 13f, R.color.text_secondary), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                r.addView(tv(Debt.inr(p.amount), 14f, R.color.text_primary, true))
                val undo = tv("  Undo", 13f, R.color.accent_text, true)
                undo.setPadding(dp(8), dp(8), 0, dp(8))
                undo.setOnClickListener {
                    MaterialAlertDialogBuilder(this)
                        .setTitle("Undo this payment?")
                        .setMessage(Debt.inr(p.amount) + " goes back onto " + p.debtName + ".")
                        .setPositiveButton("Undo") { _, _ -> bg { Db(applicationContext).deletePayment(p.id); null } }
                        .setNegativeButton("Keep", null)
                        .show()
                }
                r.addView(undo)
                c.addView(r)
            }
            list.addView(c)
        }

        // money: bank balance and cash spends
        section("Cash and bank")
        val money = card()
        val cfg = AppSettings(this)
        if (cfg.bankBalanceMs > 0L) {
            money.addView(line("Bank balance (typed by you, " + dateText(cfg.bankBalanceMs) + ")", Debt.inr(cfg.bankBalance.toDouble())))
            if (t.open > 0) money.addView(line("Balance minus all debts", Debt.inr(cfg.bankBalance - t.remaining)))
        } else {
            money.addView(tv("Type your bank balance now and then to see it next to your debt. The app never reads your bank or your messages.", 13f, R.color.text_secondary))
        }
        money.addView(btn("Update bank balance", false) { bankDialog() })
        list.addView(money)

        val sp = card()
        sp.addView(tv("Cash spends this month", 15f, R.color.text_primary, true))
        if (s.byCat.isEmpty()) {
            val n = tv("Nothing logged yet.", 13f, R.color.text_secondary)
            n.setPadding(0, dp(4), 0, dp(4))
            sp.addView(n)
        } else {
            var total = 0.0
            for (p in s.byCat) total += p.second
            for (p in s.byCat) sp.addView(line(p.first, Debt.inr(p.second)))
            sp.addView(line("Total", Debt.inr(total), R.color.text_primary, R.color.text_primary))
        }
        sp.addView(btn("Add a spend", true) { spendDialog() })
        for (r in s.spends) {
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.addView(tv(dateText(r.t) + "  " + r.category + (if (r.note.isNotBlank()) "  (" + r.note + ")" else ""), 13f, R.color.text_secondary),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(tv(Debt.inr(r.amount), 13f, R.color.text_primary, true))
            val rm = tv("  Remove", 13f, R.color.accent_text, true)
            rm.setPadding(dp(8), dp(8), 0, dp(8))
            rm.setOnClickListener { bg { Db(applicationContext).deleteSpend(r.id); null } }
            row.addView(rm)
            sp.addView(row)
        }
        list.addView(sp)

        // time
        section("Where your time went")
        list.addView(timeCard(s.time))
    }

    private fun trim(v: Double): String = if (v == Math.floor(v)) v.toInt().toString() else String.format(Locale.US, "%.1f", v)

    private fun debtCard(d: DebtRow, payFirst: Boolean): LinearLayout {
        val c = card()
        val head = if (d.type.isBlank()) d.name else d.name + "  (" + d.type + ")"
        c.addView(tv(head, 16f, R.color.text_primary, true))
        if (!d.isOpen) {
            val cl = tv("Cleared", 14f, R.color.pill_on_text, true)
            c.addView(cl)
            c.addView(btnRow(btn("Edit", false) { editDebtDialog(d) }, btn("Delete", false) { deleteDebtDialog(d) }))
            return c
        }
        c.addView(tv(Debt.inr(d.balance) + " left", 22f, R.color.text_primary, true))
        val pct = if (d.startBalance > 0.0) ((d.startBalance - d.balance) / d.startBalance * 100.0).toInt() else 0
        c.addView(bar(pct))
        c.addView(line("Interest", trim(d.rate) + "% a year, about " + Debt.inr(Debt.monthlyInterest(d)) + " a month"))
        if (d.emi > 0.0) c.addView(line("EMI", Debt.inr(d.emi) + (if (d.dueDay in 1..31) " on day " + d.dueDay else "")))
        else if (d.dueDay in 1..31) c.addView(line("Due", "day " + d.dueDay))
        if (payFirst) {
            val f = tv("Pay extra here first", 13f, R.color.accent_text, true)
            f.setPadding(0, dp(4), 0, dp(4))
            c.addView(f)
        }
        c.addView(btnRow(btn("Log payment", true) { payDialog(d) }, btn("Fix balance", false) { balanceDialog(d) }))
        c.addView(btnRow(btn("Edit", false) { editDebtDialog(d) }, btn("Delete", false) { deleteDebtDialog(d) }))
        return c
    }

    private fun timeCard(ts: TimeStats): LinearLayout {
        val c = card()
        val tabs = LinearLayout(this)
        tabs.orientation = LinearLayout.HORIZONTAL
        for ((label, days) in listOf("Today" to 1, "7 days" to 7, "30 days" to 30)) {
            tabs.addView(btn(label, timeDays == days) { timeDays = days; reload() }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(2)
                marginEnd = dp(2)
            })
        }
        c.addView(tabs)
        if (ts.onlineMs < 60_000L) {
            val n = tv("No shifts in this period yet.", 13f, R.color.text_secondary)
            n.setPadding(0, dp(8), 0, 0)
            c.addView(n)
            return c
        }
        val rest = ts.restS * 1000L
        val cust = ts.custS * 1000L
        val other = (ts.onlineMs - ts.ridingMs - rest - cust).coerceAtLeast(0L)
        fun seg(label: String, ms: Long) {
            val pct = (ms * 100.0 / ts.onlineMs).toInt()
            c.addView(line(label, hm(ms) + "  " + pct + "%"))
            c.addView(bar(pct))
        }
        val h = tv("Online " + hm(ts.onlineMs), 15f, R.color.text_primary, true)
        h.setPadding(0, dp(10), 0, dp(2))
        c.addView(h)
        seg("Riding", ts.ridingMs)
        seg("Waiting at restaurants", rest)
        seg("Waiting at customers", cust)
        seg("Stopped, other (waiting for orders, breaks)", other)
        val hours = ts.onlineMs / 3_600_000.0
        c.addView(line("Earned", Debt.inr(ts.earned) + " in " + ts.orders + " orders"))
        c.addView(line("After fuel", Debt.inr(ts.net) + ", " + Debt.inr(ts.net / hours) + " per online hour"))
        val note = tv("Waits come from closed orders only. Study time is not tracked here.", 12f, R.color.text_secondary)
        note.setPadding(0, dp(6), 0, 0)
        c.addView(note)
        return c
    }

    // ---- dialogs ----

    private fun addDebtDialog() {
        val name = edit("Name, for example Money View loan", "", false)
        val type = edit("Type, for example credit card or personal loan", "", false)
        val bal = edit("What is left to pay, in ₹", "", true)
        val rate = edit("Interest rate, % a year", "", true)
        val emi = edit("Monthly EMI in ₹ (leave empty for a card)", "", true)
        val due = edit("Due day of the month, 1 to 31 (optional)", "", true)
        form("Add a debt", "Add", listOf(name, type, bal, rate, emi, due)) {
            val b = num(bal)
            val r = num(rate)
            when {
                name.text.toString().isBlank() -> { say("Type a name"); false }
                b == null || b <= 0.0 -> { say("Type what is left to pay"); false }
                r == null || r < 0.0 -> { say("Type the interest rate, 0 if none"); false }
                else -> {
                    val nm = name.text.toString().trim()
                    val tp = type.text.toString().trim()
                    val em = num(emi) ?: 0.0
                    val dd = (num(due) ?: 0.0).toInt().let { if (it in 1..31) it else 0 }
                    val app = applicationContext
                    bg {
                        Db(app).addDebt(nm, tp, b, r, em, dd)
                        val cfg = AppSettings(app)
                        if (cfg.debtTrackStartMs == 0L) cfg.debtTrackStartMs = startOfDay()
                        Debt.check(app, null)
                        null
                    }
                    true
                }
            }
        }
    }

    private fun editDebtDialog(d: DebtRow) {
        val name = edit("Name", d.name, false)
        val type = edit("Type", d.type, false)
        val rate = edit("Interest rate, % a year", trim(d.rate), true)
        val emi = edit("Monthly EMI in ₹", if (d.emi > 0.0) trim(d.emi) else "", true)
        val due = edit("Due day of the month (optional)", if (d.dueDay in 1..31) d.dueDay.toString() else "", true)
        form("Edit " + d.name, "Save", listOf(name, type, rate, emi, due)) {
            val r = num(rate)
            if (name.text.toString().isBlank()) { say("Type a name"); false }
            else if (r == null || r < 0.0) { say("Type the interest rate"); false }
            else {
                val nm = name.text.toString().trim()
                val tp = type.text.toString().trim()
                val em = num(emi) ?: 0.0
                val dd = (num(due) ?: 0.0).toInt().let { if (it in 1..31) it else 0 }
                bg { Db(applicationContext).updateDebt(d.id, nm, tp, r, em, dd); null }
                true
            }
        }
    }

    private fun payDialog(d: DebtRow) {
        val amt = edit("Amount paid, in ₹", if (d.emi > 0.0) trim(d.emi) else "", true)
        val note = edit("Note (optional)", "", false)
        form("Log a payment to " + d.name, "Save", listOf(amt, note)) {
            val a = num(amt)
            if (a == null || a <= 0.0) { say("Type the amount"); false }
            else {
                val app = applicationContext
                val nt = note.text.toString().trim()
                bg {
                    val nb = Db(app).addPayment(d.id, System.currentTimeMillis(), a, nt)
                    Debt.check(app, if (nb <= 0.0) d.name else null)
                }
                true
            }
        }
    }

    private fun balanceDialog(d: DebtRow) {
        val bal = edit("What the lender shows is left, in ₹", trim(d.balance), true)
        val tip = tv("Use this when a statement shows a different number, for example after interest or charges were added.", 12f, R.color.text_secondary)
        form("Fix the balance of " + d.name, "Save", listOf(tip, bal)) {
            val b = num(bal)
            if (b == null || b < 0.0) { say("Type the balance, 0 if it is cleared"); false }
            else {
                val app = applicationContext
                bg {
                    Db(app).setDebtBalance(d.id, b)
                    Debt.check(app, if (b <= 0.5) d.name else null)
                }
                true
            }
        }
    }

    private fun deleteDebtDialog(d: DebtRow) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Delete " + d.name + "?")
            .setMessage("The debt and its logged payments are removed. This cannot be undone. A backup from Settings keeps a copy.")
            .setPositiveButton("Delete") { _, _ ->
                val app = applicationContext
                bg { Db(app).deleteDebt(d.id); Debt.check(app, null) }
            }
            .setNegativeButton("Keep", null)
            .show()
    }

    private fun otherDialog() {
        val cfg = AppSettings(this)
        val amt = edit("₹ a month, 0 for none", if (cfg.debtOtherMonthly > 0) cfg.debtOtherMonthly.toString() else "", true)
        val tip = tv("Money from outside riding that you put toward debt every month. It is added to your riding earnings in the debt-free date.", 12f, R.color.text_secondary)
        form("Other monthly money", "Save", listOf(tip, amt)) {
            val a = num(amt) ?: 0.0
            if (a < 0.0) { say("Type 0 or more"); false }
            else {
                cfg.debtOtherMonthly = a.toInt()
                reload()
                true
            }
        }
    }

    private fun livingDialog() {
        val cfg = AppSettings(this)
        val amt = edit("₹ a month, 0 for none", if (cfg.debtLivingMonthly > 0) cfg.debtLivingMonthly.toString() else "", true)
        val tip = tv("What you must spend each month before any debt payment: food, rent, phone, petrol you do not already count. It is taken off your monthly money in the debt-free date, so the date is more honest. EMIs are still paid first.", 12f, R.color.text_secondary)
        form("Monthly living costs", "Save", listOf(tip, amt)) {
            val a = num(amt) ?: 0.0
            if (a < 0.0) { say("Type 0 or more"); false }
            else {
                cfg.debtLivingMonthly = a.toInt()
                reload()
                true
            }
        }
    }

    private fun bankDialog() {
        val cfg = AppSettings(this)
        val amt = edit("Balance in ₹", if (cfg.bankBalanceMs > 0L) trim(cfg.bankBalance.toDouble()) else "", true)
        form("Bank balance", "Save", listOf(amt)) {
            val a = num(amt)
            if (a == null) { say("Type the balance"); false }
            else {
                cfg.bankBalance = a.toFloat()
                cfg.bankBalanceMs = System.currentTimeMillis()
                reload()
                true
            }
        }
    }

    private fun spendDialog() {
        val amt = edit("Amount in ₹", "", true)
        val sp = Spinner(this)
        sp.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, cats)
        val note = edit("Note (optional)", "", false)
        form("Add a cash spend", "Save", listOf(amt, sp, note)) {
            val a = num(amt)
            if (a == null || a <= 0.0) { say("Type the amount"); false }
            else {
                val cat = cats[sp.selectedItemPosition.coerceIn(0, cats.size - 1)]
                val nt = note.text.toString().trim()
                bg { Db(applicationContext).addSpend(System.currentTimeMillis(), a, cat, nt); null }
                true
            }
        }
    }
}

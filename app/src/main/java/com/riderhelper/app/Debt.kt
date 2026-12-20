package com.riderhelper.app

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * The money side of the debts: totals, the debt-free estimate, which debt to pay extra on first, and milestones.
 * Everything stays on the phone. Balances change only when you log a payment or fix a balance by hand.
 */
object Debt {
    class Totals(val remaining: Double, val startTotal: Double, val monthlyInterest: Double, val open: Int, val closed: Int)

    /** months = -1 when there is not enough riding data yet; done = false when 20 years is not enough. */
    class Plan(val months: Int, val done: Boolean, val budget: Double, val living: Double = 0.0)

    private val steps = intArrayOf(25, 50, 75, 100)

    /** 285000 becomes "₹2,85,000" */
    fun inr(v: Double): String {
        val neg = v < -0.5
        val n = Math.round(Math.abs(v))
        var s = n.toString()
        if (s.length > 3) {
            val last3 = s.takeLast(3)
            var rest = s.dropLast(3)
            val sb = StringBuilder()
            while (rest.length > 2) {
                sb.insert(0, "," + rest.takeLast(2))
                rest = rest.dropLast(2)
            }
            s = rest + sb.toString() + "," + last3
        }
        return (if (neg) "-" else "") + "₹" + s
    }

    fun totals(ds: List<DebtRow>): Totals {
        var rem = 0.0
        var start = 0.0
        var interest = 0.0
        var open = 0
        var closed = 0
        for (d in ds) {
            start += d.startBalance
            if (d.isOpen) {
                rem += d.balance
                interest += d.balance * d.rate / 1200.0
                open++
            } else closed++
        }
        return Totals(rem, start, interest, open, closed)
    }

    fun progressPct(t: Totals): Int =
        if (t.startTotal <= 0.0) 0 else (((t.startTotal - t.remaining) / t.startTotal) * 100.0).toInt().coerceIn(0, 100)

    /** The open debt that costs the most interest per rupee: extra money goes here first. */
    fun payFirst(ds: List<DebtRow>): DebtRow? = ds.filter { it.isOpen }.maxByOrNull { it.rate }

    fun monthlyInterest(d: DebtRow): Double = d.balance * d.rate / 1200.0

    /** Rider earnings after fuel from [fromMs] until now. */
    fun netSince(ctx: Context, fromMs: Long): Double {
        val db = Db(ctx)
        val cfg = AppSettings(ctx)
        val now = System.currentTimeMillis()
        val activeId = if (TrackingState.active) TrackingState.shiftId else -1L
        var km = db.sumDistanceSince(fromMs, activeId) / 1000.0
        if (TrackingState.active && TrackingState.startMs >= fromMs) km += TrackingState.distanceM / 1000.0
        return db.earningsSum(fromMs, now + 1) - km * cfg.costPerKm()
    }

    /** Net rider income per month at the pace of the last 30 days (0 until there are 3 days of data). */
    fun monthlyNet(ctx: Context): Double {
        val db = Db(ctx)
        val now = System.currentTimeMillis()
        val day = 86_400_000L
        var first = now
        for (r in db.listShifts()) if (r.startMs < first) first = r.startMs
        val covered = ((now - first) / day.toDouble()).coerceAtMost(30.0)
        if (covered < 3.0) return 0.0
        val net = netSince(ctx, now - 30 * day)
        return (net / covered * 30.0).coerceAtLeast(0.0)
    }

    /**
     * Month by month: interest is added, every EMI is paid, and whatever is left of the monthly money goes to the
     * highest interest rate first. The EMIs are due whatever you earn, so the money is never less than the EMIs.
     */
    fun plan(ctx: Context, ds: List<DebtRow>): Plan? {
        val open = ds.filter { it.isOpen }
        if (open.isEmpty()) return null
        val sumEmi = open.sumOf { it.emi }
        val cfg = AppSettings(ctx)
        val other = cfg.debtOtherMonthly.toDouble()
        val living = cfg.debtLivingMonthly.toDouble()
        val earn = monthlyNet(ctx)
        if (earn <= 0.0 && other <= 0.0 && sumEmi <= 0.0) return Plan(-1, false, 0.0, living)
        // living costs come off first; the EMIs are due whatever is left
        val budget = maxOf(earn + other - living, sumEmi)
        val p = simulate(open, budget)
        return Plan(p.months, p.done, p.budget, living)
    }

    fun simulate(open: List<DebtRow>, budget: Double): Plan {
        val n = open.size
        val bal = DoubleArray(n) { open[it].balance }
        val order = open.indices.sortedByDescending { open[it].rate }
        var month = 0
        while (month < 240) {
            month++
            for (i in 0 until n) bal[i] += bal[i] * open[i].rate / 1200.0
            var left = budget
            for (i in 0 until n) {
                val p = minOf(open[i].emi, bal[i], left)
                if (p > 0.0) {
                    bal[i] -= p
                    left -= p
                }
            }
            for (i in order) {
                if (left <= 0.0) break
                val p = minOf(bal[i], left)
                bal[i] -= p
                left -= p
            }
            if (bal.all { it <= 0.5 }) return Plan(month, true, budget)
        }
        return Plan(240, false, budget)
    }

    fun etaDate(months: Int): String {
        val c = Calendar.getInstance()
        c.add(Calendar.MONTH, months)
        return SimpleDateFormat("MMM yyyy", Locale.ENGLISH).format(c.time)
    }

    /** Short line for the Home card. */
    fun etaShort(plan: Plan?): String = when {
        plan == null -> "no estimate yet"
        plan.months < 0 -> "ride a few days for a debt-free date"
        !plan.done -> "this pace does not clear it yet"
        else -> "debt-free by " + etaDate(plan.months)
    }

    private fun livingNote(plan: Plan): String =
        if (plan.living > 0.5) " (after " + inr(plan.living) + " living costs)" else ""

    /** Longer sentence for the Debt screen. */
    fun etaLong(plan: Plan?): String = when {
        plan == null -> "Add a debt to see a debt-free date."
        plan.months < 0 -> "Ride a few days first. The date comes from your earnings after fuel over the last 30 days, or set other monthly money below."
        !plan.done -> "At about " + inr(plan.budget) + " a month" + livingNote(plan) + " the interest keeps up with what you pay. Pay more, or cut the highest rate first."
        else -> "At about " + inr(plan.budget) + " a month" + livingNote(plan) + " you are debt-free by " + etaDate(plan.months) + " (" + plan.months + " months)."
    }

    /**
     * Call after a payment or a balance fix. Returns the message to show when a debt was cleared or the total
     * crossed 25, 50, 75 or 100 per cent, otherwise null. The remembered step also drops when you add a new debt.
     */
    fun check(ctx: Context, clearedName: String?): String? {
        val cfg = AppSettings(ctx)
        val t = totals(Db(ctx).listDebts())
        if (t.startTotal <= 0.0) return null
        val pct = progressPct(t)
        val floor = steps.lastOrNull { pct >= it } ?: 0
        val sb = StringBuilder()
        if (clearedName != null) sb.append(clearedName).append(" is cleared. One bill fewer to carry.")
        if (floor > cfg.debtMilestone) {
            if (sb.isNotEmpty()) sb.append("\n\n")
            if (floor >= 100 && t.open == 0) sb.append("Every debt is paid. You are debt-free.")
            else sb.append(floor).append("% of your debt is paid. ").append(inr(t.remaining)).append(" to go.")
        }
        if (cfg.debtMilestone != floor) cfg.debtMilestone = floor
        return if (sb.isEmpty()) null else sb.toString()
    }
}

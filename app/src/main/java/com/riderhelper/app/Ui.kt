package com.riderhelper.app

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.os.Build
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

fun Context.col(id: Int): Int = ContextCompat.getColor(this, id)

fun Context.tv(text: String, sp: Float, colorRes: Int, bold: Boolean = false): TextView {
    val t = TextView(this)
    t.text = text
    t.textSize = sp
    t.setTextColor(col(colorRes))
    if (bold) t.setTypeface(t.typeface, Typeface.BOLD)
    return t
}

/** A rounded card that follows the light/dark theme. */
fun Context.card(): LinearLayout {
    val c = LinearLayout(this)
    c.orientation = LinearLayout.VERTICAL
    c.background = ContextCompat.getDrawable(this, R.drawable.card_bg)
    c.setPadding(dp(16), dp(14), dp(16), dp(14))
    val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    lp.bottomMargin = dp(10)
    c.layoutParams = lp
    return c
}

fun Context.tile(label: String, value: String): LinearLayout {
    val c = LinearLayout(this)
    c.orientation = LinearLayout.VERTICAL
    c.background = ContextCompat.getDrawable(this, R.drawable.card_bg)
    c.setPadding(dp(14), dp(12), dp(14), dp(12))
    c.addView(tv(label, 12f, R.color.text_secondary))
    c.addView(tv(value, 20f, R.color.text_primary, true))
    return c
}

fun Context.tileRow(a: View, b: View): LinearLayout {
    val row = LinearLayout(this)
    row.orientation = LinearLayout.HORIZONTAL
    val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    lp.bottomMargin = dp(10)
    row.layoutParams = lp
    val la = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    la.marginEnd = dp(5)
    val lb = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    lb.marginStart = dp(5)
    a.layoutParams = la
    b.layoutParams = lb
    row.addView(a)
    row.addView(b)
    return row
}

/** Page header (follows the phone colours) with the scooter picture, used at the top of the inner screens. */
fun Context.banner(title: String, sub: String = ""): View {
    val f = LinearLayout(this)
    f.orientation = LinearLayout.HORIZONTAL
    f.gravity = Gravity.CENTER_VERTICAL
    f.background = ContextCompat.getDrawable(this, R.drawable.hero_bg)
    f.setPadding(dp(20), dp(16), dp(16), dp(22))
    val texts = LinearLayout(this)
    texts.orientation = LinearLayout.VERTICAL
    texts.addView(tv(title, 28f, R.color.hero_text, true))
    if (sub.isNotBlank()) texts.addView(tv(sub, 13f, R.color.hero_sub))
    f.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    val img = ImageView(this)
    img.setImageResource(R.drawable.ill_scooter_small)
    img.contentDescription = "Scooter"
    f.addView(img)
    return f
}

/** Bottom tab bar: Home, History, Calc, Settings. [current] is 0 to 3. */
fun AppCompatActivity.buildNav(current: Int): View {
    val bar = LinearLayout(this)
    bar.orientation = LinearLayout.HORIZONTAL
    bar.background = ContextCompat.getDrawable(this, R.drawable.nav_bg)
    bar.setPadding(dp(8), dp(8), dp(8), dp(8))
    val tabs = listOf(
        Triple("Home", R.drawable.ic_nav_home, MainActivity::class.java),
        Triple("History", R.drawable.ic_nav_history, HistoryActivity::class.java),
        Triple("Calc", R.drawable.ic_nav_calc, CalcActivity::class.java),
        Triple("Settings", R.drawable.ic_nav_settings, SettingsActivity::class.java)
    )
    tabs.forEachIndexed { i, t ->
        val active = i == current
        val item = LinearLayout(this)
        item.orientation = LinearLayout.VERTICAL
        item.gravity = Gravity.CENTER_HORIZONTAL
        val pill = LinearLayout(this)
        pill.gravity = Gravity.CENTER
        if (active) pill.background = ContextCompat.getDrawable(this, R.drawable.nav_active)
        val icon = ImageView(this)
        icon.setImageResource(t.second)
        icon.imageTintList = ColorStateList.valueOf(col(if (active) R.color.nav_pill_on else R.color.nav_idle))
        pill.addView(icon, LinearLayout.LayoutParams(dp(24), dp(24)))
        item.addView(pill, LinearLayout.LayoutParams(dp(60), dp(32)))
        val label = tv(t.first, 11f, if (active) R.color.text_primary else R.color.nav_idle, active)
        label.gravity = Gravity.CENTER
        item.addView(label)
        item.setOnClickListener {
            if (!active) {
                val intent = Intent(this, t.third)
                if (t.third == MainActivity::class.java) {
                    intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                startActivity(intent)
                if (current != 0) finish()
            }
        }
        bar.addView(item, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    }
    return bar
}

/** Puts [content] above the bottom tab bar. */
fun AppCompatActivity.withNav(content: View, current: Int): View {
    val page = LinearLayout(this)
    page.orientation = LinearLayout.VERTICAL
    page.setBackgroundColor(col(R.color.app_bg))
    page.addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
    page.addView(buildNav(current))
    return page
}

/**
 * Soft tick while the user scrolls. Pages tick every ~40 dp of travel, lists tick as each row passes.
 * Follows the phone's own touch-feedback setting, and the "scroll haptics" switch in Settings.
 */
fun AppCompatActivity.scrollHaptics() {
    if (!AppSettings(this).scrollHaptics) return
    val step = dp(40)
    val minGapMs = 30L
    var lastMs = 0L

    fun tick(v: View) {
        val now = System.currentTimeMillis()
        if (now - lastMs < minGapMs) return
        lastMs = now
        val kind = if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.SEGMENT_FREQUENT_TICK
        else HapticFeedbackConstants.CLOCK_TICK
        v.performHapticFeedback(kind)
    }

    fun walk(v: View) {
        when (v) {
            is ScrollView -> {
                var acc = 0
                v.setOnScrollChangeListener { view, _, y, _, oldY ->
                    acc += Math.abs(y - oldY)
                    if (acc >= step) {
                        acc = 0
                        tick(view)
                    }
                }
            }
            is AbsListView -> {
                var first = -1
                v.setOnScrollListener(object : AbsListView.OnScrollListener {
                    override fun onScrollStateChanged(view: AbsListView?, scrollState: Int) {}
                    override fun onScroll(view: AbsListView, firstVisibleItem: Int, visibleItemCount: Int, totalItemCount: Int) {
                        if (first != -1 && firstVisibleItem != first) tick(view)
                        first = firstVisibleItem
                    }
                })
            }
        }
        if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
    }
    walk(window.decorView)
}

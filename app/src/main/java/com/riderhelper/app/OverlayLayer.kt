package com.riderhelper.app

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView

enum class Style { GOOD, OK, BAD, NEUTRAL }

data class OverlayItem(
    val lines: List<String>,
    val style: Style,
    val top: Int? = null,
    val above: Int? = null,
    val left: Int? = null,
    val right: Int? = null,
    val centerX: Boolean = false,
    val maxW: Int? = null,
    val photo: android.graphics.Bitmap? = null
)

/**
 * One full-screen window on top of Choice that holds the badges and, in duty mode,
 * the dim layer. It is an accessibility overlay, so it needs no separate "display over
 * other apps" permission. It lets touches through, except while dimmed, when the first
 * touch only brightens the screen.
 */
class OverlayLayer(private val ctx: Context) {
    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val root = FrameLayout(ctx)
    private var lp: WindowManager.LayoutParams? = null
    private var attached = false
    private var dimOn = false
    private var awakeOn = false

    /** where the badges are right now, so a screenshot reader can ignore them */
    @Volatile var rects: List<android.graphics.Rect> = emptyList()

    /** called when the dimmed screen is touched */
    var onTouch: (() -> Unit)? = null

    init {
        root.setOnTouchListener { _, ev ->
            if (dimOn && ev.action == MotionEvent.ACTION_DOWN) onTouch?.invoke()
            dimOn
        }
    }

    private fun flags(): Int {
        var f = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        if (!dimOn) f = f or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        if (awakeOn) f = f or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        return f
    }

    private fun attach() {
        if (attached) return
        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            flags(),
            PixelFormat.TRANSLUCENT
        )
        p.gravity = Gravity.TOP or Gravity.START
        if (Build.VERSION.SDK_INT >= 28) {
            p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        try {
            wm.addView(root, p)
            lp = p
            attached = true
        } catch (e: Exception) {
            attached = false
        }
    }

    /**
     * dim: cover the screen with a dark layer (dimPercent = how dark).
     * awake: keep the screen from timing out and locking.
     */
    fun setMode(dim: Boolean, awake: Boolean, dimPercent: Int) {
        if (!dim && !awake && !attached) return
        attach()
        if (!attached) return
        val alpha = if (dim) (255 * dimPercent / 100).coerceIn(0, 245) else 0
        root.setBackgroundColor(Color.argb(alpha, 0, 0, 0))
        if (dim != dimOn || awake != awakeOn) {
            dimOn = dim
            awakeOn = awake
            val p = lp ?: return
            p.flags = flags()
            try {
                wm.updateViewLayout(root, p)
            } catch (e: Exception) {
            }
        }
    }

    fun show(items: List<OverlayItem>) {
        attach()
        if (!attached) return
        root.removeAllViews()
        val dm = ctx.resources.displayMetrics
        val w = dm.widthPixels
        val h = dm.heightPixels
        val placed = ArrayList<android.graphics.Rect>()
        val gap = ctx.dp(4)
        for (item in items) {
            val v = build(item)
            val lp = v.layoutParams as FrameLayout.LayoutParams
            val vw = v.measuredWidth
            val vh = v.measuredHeight
            val left = when {
                item.centerX -> (w - vw) / 2
                item.right != null -> w - item.right - vw
                else -> item.left ?: 0
            }
            var top = lp.topMargin
            fun rect() = android.graphics.Rect(left, top, left + vw, top + vh)
            // Push a badge clear of any badge already placed: up if it hangs above a button, else down.
            val up = item.above != null
            var guard = 0
            while (guard < 12) {
                val hit = placed.firstOrNull { android.graphics.Rect.intersects(it, rect()) } ?: break
                top = if (up) hit.top - vh - gap else hit.bottom + gap
                if (top < 0) top = 0
                if (top + vh > h) top = (hit.top - vh - gap).coerceAtLeast(0)
                guard++
            }
            lp.topMargin = top
            placed.add(rect())
            root.addView(v)
        }
        rects = ArrayList(placed)
    }

    fun clear() {
        rects = emptyList()
        if (attached) root.removeAllViews()
    }

    fun detach() {
        if (attached) {
            try {
                wm.removeView(root)
            } catch (e: Exception) {
            }
            attached = false
            dimOn = false
            awakeOn = false
        }
    }

    private fun build(item: OverlayItem): View {
        val photo = item.photo
        if (photo == null) return buildText(item)
        // photo on the left, the same text chip on the right
        val tv = buildText(item, plain = true)
        val box = android.widget.LinearLayout(ctx)
        box.orientation = android.widget.LinearLayout.HORIZONTAL
        box.gravity = Gravity.CENTER_VERTICAL
        val bg = GradientDrawable()
        bg.cornerRadius = ctx.dp(12).toFloat()
        bg.setColor(Color.parseColor("#263238"))
        box.background = bg
        box.setPadding(ctx.dp(5), ctx.dp(5), ctx.dp(2), ctx.dp(5))
        val iv = android.widget.ImageView(ctx)
        iv.setImageBitmap(photo)
        iv.scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
        iv.outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(v: View, o: android.graphics.Outline) {
                o.setRoundRect(0, 0, v.width, v.height, ctx.dp(8).toFloat())
            }
        }
        iv.clipToOutline = true
        box.addView(iv, android.widget.LinearLayout.LayoutParams(ctx.dp(72), ctx.dp(72)))
        box.addView(tv, android.widget.LinearLayout.LayoutParams(
            android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT))
        box.measure(
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        place(box, item)
        return box
    }

    private fun buildText(item: OverlayItem, plain: Boolean = false): View {
        val tv = TextView(ctx)
        val sb = SpannableStringBuilder()
        item.lines.forEachIndexed { i, line ->
            if (i > 0) sb.append('\n')
            val start = sb.length
            sb.append(line)
            if (i == 0) sb.setSpan(StyleSpan(Typeface.BOLD), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            else sb.setSpan(RelativeSizeSpan(0.85f), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        tv.text = sb
        tv.textSize = 14f
        item.maxW?.let { tv.maxWidth = if (plain) (it - ctx.dp(84)).coerceAtLeast(ctx.dp(100)) else it }
        tv.setPadding(ctx.dp(10), ctx.dp(5), ctx.dp(10), ctx.dp(5))
        val bg = GradientDrawable()
        bg.cornerRadius = ctx.dp(10).toFloat()
        val fg: Int
        when (item.style) {
            Style.GOOD -> { bg.setColor(Color.parseColor("#2E7D32")); fg = Color.WHITE }
            Style.OK -> { bg.setColor(Color.parseColor("#F9A825")); fg = Color.parseColor("#1B1B1A") }
            Style.BAD -> { bg.setColor(Color.parseColor("#C62828")); fg = Color.WHITE }
            Style.NEUTRAL -> { bg.setColor(Color.parseColor("#263238")); fg = Color.WHITE }
        }
        tv.setTextColor(fg)
        if (plain) {
            tv.setTextColor(Color.WHITE)
            tv.setPadding(ctx.dp(8), ctx.dp(2), ctx.dp(8), ctx.dp(2))
            return tv
        }
        tv.background = bg
        tv.measure(
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        place(tv, item)
        return tv
    }

    private fun place(v: View, item: OverlayItem) {
        val params = FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT)
        val above = item.above
        val top = item.top
        params.topMargin = when {
            above != null -> (above - v.measuredHeight - ctx.dp(10)).coerceAtLeast(0)
            top != null -> top
            else -> 0
        }
        var g = Gravity.TOP
        val right = item.right
        if (item.centerX) {
            g = g or Gravity.CENTER_HORIZONTAL
        } else if (right != null) {
            g = g or Gravity.END
            params.rightMargin = right
        } else {
            g = g or Gravity.START
            params.leftMargin = item.left ?: 0
        }
        params.gravity = g
        v.layoutParams = params
    }
}

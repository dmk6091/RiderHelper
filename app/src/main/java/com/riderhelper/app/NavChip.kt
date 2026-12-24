package com.riderhelper.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The chip shown over a map app (restaurant name with photo, or the customer address).
 * It is its own small window, so only the chip catches touches and the map stays usable.
 * Drag it anywhere; tap the photo to see it large; tap the large photo to close it.
 */
class NavChip(private val ctx: Context, private val cfg: AppSettings) {
    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val handler = Handler(Looper.getMainLooper())
    private var chip: View? = null
    private var chipLp: WindowManager.LayoutParams? = null
    private var big: View? = null
    private var sig = ""

    private fun baseFlags() = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS

    fun show(lines: List<String>, photo: Bitmap?, topMode: Boolean, maxW: Int, onOpen: (() -> Unit)? = null, onBlock: (() -> Unit)? = null) {
        val s = lines.joinToString("|") + "#" + (photo != null) + "#" + topMode + "#" + cfg.photoTapOn + "#" + (onOpen != null) + "#" + (onBlock != null)
        if (s == sig && chip?.isAttachedToWindow == true) return
        removeChip()
        val dm = ctx.resources.displayMetrics
        val title = lines.firstOrNull().orEmpty()
        val box = LinearLayout(ctx)
        box.orientation = LinearLayout.HORIZONTAL
        box.gravity = Gravity.CENTER_VERTICAL
        val bg = GradientDrawable()
        bg.cornerRadius = ctx.dp(12).toFloat()
        bg.setColor(Color.parseColor("#263238"))
        box.background = bg
        var iv: ImageView? = null
        if (photo != null) {
            box.setPadding(ctx.dp(5), ctx.dp(5), ctx.dp(2), ctx.dp(5))
            iv = ImageView(ctx)
            iv.setImageBitmap(photo)
            iv.scaleType = ImageView.ScaleType.CENTER_CROP
            iv.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, o: android.graphics.Outline) {
                    o.setRoundRect(0, 0, v.width, v.height, ctx.dp(8).toFloat())
                }
            }
            iv.clipToOutline = true
            box.addView(iv, LinearLayout.LayoutParams(ctx.dp(72), ctx.dp(72)))
        } else {
            box.setPadding(ctx.dp(2), ctx.dp(2), ctx.dp(2), ctx.dp(2))
        }
        val tv = TextView(ctx)
        val sb = SpannableStringBuilder()
        lines.forEachIndexed { i, line ->
            if (i > 0) sb.append('\n')
            val st = sb.length
            sb.append(line)
            if (i == 0) sb.setSpan(StyleSpan(Typeface.BOLD), st, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            else sb.setSpan(RelativeSizeSpan(0.85f), st, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        tv.text = sb
        tv.textSize = 14f
        tv.setTextColor(Color.WHITE)
        tv.maxWidth = (maxW - ctx.dp((if (photo != null) 84 else 4) + (if (onOpen != null) 66 else 0) + (if (onBlock != null) 46 else 0))).coerceAtLeast(ctx.dp(100))
        tv.setPadding(ctx.dp(if (photo != null) 8 else 10), ctx.dp(5), ctx.dp(10), ctx.dp(5))
        box.addView(tv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        var actView: TextView? = null
        if (onOpen != null) {
            val a = TextView(ctx)
            a.text = "OSM ↗"
            a.textSize = 12f
            a.setTypeface(a.typeface, Typeface.BOLD)
            a.setTextColor(Color.WHITE)
            a.setPadding(ctx.dp(8), ctx.dp(8), ctx.dp(8), ctx.dp(8))
            val abg = GradientDrawable()
            abg.cornerRadius = ctx.dp(8).toFloat()
            abg.setColor(Color.parseColor("#455A64"))
            a.background = abg
            val alp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            alp.marginStart = ctx.dp(2)
            alp.marginEnd = ctx.dp(6)
            box.addView(a, alp)
            actView = a
        }
        var blockView: TextView? = null
        if (onBlock != null) {
            val a = TextView(ctx)
            a.text = "⛔"
            a.textSize = 16f
            a.setTextColor(Color.WHITE)
            a.gravity = Gravity.CENTER
            a.setPadding(ctx.dp(8), ctx.dp(6), ctx.dp(8), ctx.dp(6))
            val abg = GradientDrawable()
            abg.cornerRadius = ctx.dp(8).toFloat()
            abg.setColor(Color.parseColor("#A32D2D"))
            a.background = abg
            a.contentDescription = "Block this place, no return orders"
            val alp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            alp.marginStart = ctx.dp(2)
            alp.marginEnd = ctx.dp(6)
            box.addView(a, alp)
            blockView = a
        }
        val blk = blockView
        val act = actView
        box.measure(
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val w = box.measuredWidth
        val h = box.measuredHeight

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, baseFlags(), PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.START
        val sx = cfg.navChipX
        val sy = cfg.navChipY
        if (sx >= 0 && sy >= 0) {
            lp.x = sx.coerceIn(0, (dm.widthPixels - w).coerceAtLeast(0))
            lp.y = sy.coerceIn(0, (dm.heightPixels - h).coerceAtLeast(0))
        } else {
            lp.x = ctx.dp(12)
            lp.y = if (topMode) (dm.heightPixels * 0.13).toInt()
            else (dm.heightPixels * 0.80).toInt() - ctx.dp(10) - h
        }

        val slop = ViewConfiguration.get(ctx).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var moved = false
        var onPhoto = false
        var onAct = false
        var onBlk = false
        box.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX
                    downY = e.rawY
                    startX = lp.x
                    startY = lp.y
                    moved = false
                    val p = iv
                    onPhoto = p != null && e.x >= p.left && e.x <= p.right && e.y >= p.top && e.y <= p.bottom
                    onAct = act != null && e.x >= act.left && e.x <= act.right && e.y >= act.top && e.y <= act.bottom
                    onBlk = blk != null && e.x >= blk.left && e.x <= blk.right && e.y >= blk.top && e.y <= blk.bottom
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (!moved && Math.hypot(dx.toDouble(), dy.toDouble()) > slop) moved = true
                    if (moved) {
                        lp.x = (startX + dx).toInt().coerceIn(0, (dm.widthPixels - v.width).coerceAtLeast(0))
                        lp.y = (startY + dy).toInt().coerceIn(0, (dm.heightPixels - v.height).coerceAtLeast(0))
                        try {
                            wm.updateViewLayout(v, lp)
                        } catch (ex: Exception) {
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) {
                        cfg.navChipX = lp.x
                        cfg.navChipY = lp.y
                    } else if (onBlk && onBlock != null) {
                        onBlock()
                    } else if (onAct && onOpen != null) {
                        onOpen()
                    } else if (onPhoto && photo != null && cfg.photoTapOn) {
                        enlarge(photo, title)
                    }
                    true
                }
                else -> true
            }
        }
        try {
            wm.addView(box, lp)
            chip = box
            chipLp = lp
            sig = s
        } catch (e: Exception) {
            chip = null
        }
    }

    private fun enlarge(photo: Bitmap, title: String) {
        closeBig()
        val dm = ctx.resources.displayMetrics
        val root = FrameLayout(ctx)
        root.setBackgroundColor(Color.argb(210, 0, 0, 0))
        val col = LinearLayout(ctx)
        col.orientation = LinearLayout.VERTICAL
        col.gravity = Gravity.CENTER_HORIZONTAL
        val side = (dm.widthPixels * 0.9).toInt()
        val iv = ImageView(ctx)
        iv.setImageBitmap(photo)
        iv.scaleType = ImageView.ScaleType.CENTER_CROP
        iv.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: android.graphics.Outline) {
                o.setRoundRect(0, 0, v.width, v.height, ctx.dp(16).toFloat())
            }
        }
        iv.clipToOutline = true
        col.addView(iv, LinearLayout.LayoutParams(side, side))
        val cap = TextView(ctx)
        cap.text = title
        cap.setTextColor(Color.WHITE)
        cap.textSize = 18f
        cap.typeface = Typeface.DEFAULT_BOLD
        cap.setPadding(0, ctx.dp(12), 0, 0)
        col.addView(cap)
        val hint = TextView(ctx)
        hint.text = "Tap anywhere to close"
        hint.setTextColor(Color.parseColor("#B0BEC5"))
        hint.textSize = 12f
        col.addView(hint)
        root.addView(col, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        root.setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_UP) closeBig()
            true
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, baseFlags(), PixelFormat.TRANSLUCENT
        )
        try {
            wm.addView(root, lp)
            big = root
            handler.postDelayed({ closeBig() }, 20_000L)
        } catch (e: Exception) {
            big = null
        }
    }

    private fun closeBig() {
        big?.let {
            try {
                wm.removeView(it)
            } catch (e: Exception) {
            }
        }
        big = null
    }

    private fun removeChip() {
        chip?.let {
            try {
                wm.removeView(it)
            } catch (e: Exception) {
            }
        }
        chip = null
        chipLp = null
        sig = ""
    }

    fun hide() {
        handler.removeCallbacksAndMessages(null)
        closeBig()
        removeChip()
    }
}

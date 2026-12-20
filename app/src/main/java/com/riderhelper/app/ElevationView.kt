package com.riderhelper.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import androidx.core.content.ContextCompat
import java.util.Locale

/** Simple elevation profile: distance along the bottom, height up the side. */
class ElevationView(ctx: Context) : View(ctx) {
    private var xs = FloatArray(0)
    private var ys = FloatArray(0)

    private val accent = ContextCompat.getColor(ctx, R.color.accent)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = accent
        strokeWidth = 5f
        style = Paint.Style.STROKE
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = (accent and 0x00FFFFFF) or (0x40 shl 24)
        style = Paint.Style.FILL
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 32f
        val ta = ctx.obtainStyledAttributes(intArrayOf(android.R.attr.textColorSecondary))
        color = ta.getColor(0, Color.GRAY)
        ta.recycle()
    }

    fun setData(x: FloatArray, y: FloatArray) {
        xs = x
        ys = y
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (xs.size < 2) {
            canvas.drawText("Not enough elevation data for this shift", 20f, height / 2f, text)
            return
        }
        val left = 130f
        val right = width - 30f
        val top = 40f
        val bottom = height - 80f
        var minY = ys.min()
        var maxY = ys.max()
        if (maxY - minY < 10f) {
            val mid = (maxY + minY) / 2f
            minY = mid - 5f
            maxY = mid + 5f
        }
        val maxX = if (xs.last() > 0f) xs.last() else 1f

        val path = Path()
        for (i in xs.indices) {
            val x = left + xs[i] / maxX * (right - left)
            val y = bottom - (ys[i] - minY) / (maxY - minY) * (bottom - top)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        val area = Path(path)
        area.lineTo(right, bottom)
        area.lineTo(left, bottom)
        area.close()
        canvas.drawPath(area, fill)
        canvas.drawPath(path, line)

        canvas.drawText("${maxY.toInt()} m", 4f, top + 12f, text)
        canvas.drawText("${minY.toInt()} m", 4f, bottom, text)
        canvas.drawText("0 km", left, bottom + 55f, text)
        val end = String.format(Locale.US, "%.1f km", maxX / 1000f)
        canvas.drawText(end, right - text.measureText(end), bottom + 55f, text)
    }
}

package com.benchscope

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import kotlin.math.min

/** Crosshair / grid reticle plus a short-lived focus ring. */
class OverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    enum class Mode(val label: String) { NONE("Off"), CROSSHAIR("Crosshair"), GRID("Grid") }

    var mode: Mode = Mode.CROSSHAIR
        set(value) { field = value; invalidate() }

    private val d = resources.displayMetrics.density
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xCC00E676.toInt(); style = Paint.Style.STROKE; strokeWidth = 1.5f * d
    }
    private val faint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x5500E676; style = Paint.Style.STROKE; strokeWidth = 1f * d
    }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFD600.toInt(); style = Paint.Style.STROKE; strokeWidth = 2f * d
    }

    private var ringX = 0f
    private var ringY = 0f
    private var ringUntil = 0L

    fun showFocusRing(x: Float, y: Float) {
        ringX = x; ringY = y
        ringUntil = SystemClock.uptimeMillis() + 900
        invalidate()
        postInvalidateDelayed(950)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w / 2f
        val cy = h / 2f
        when (mode) {
            Mode.NONE -> Unit
            Mode.CROSSHAIR -> drawCrosshair(canvas, cx, cy, min(w, h))
            Mode.GRID -> {
                val cols = 12
                val step = w / cols
                var x = step
                while (x < w) { canvas.drawLine(x, 0f, x, h, faint); x += step }
                var y = cy % step
                while (y < h) { canvas.drawLine(0f, y, w, y, faint); y += step }
                drawCrosshair(canvas, cx, cy, min(w, h))
            }
        }
        if (SystemClock.uptimeMillis() < ringUntil) {
            val r = 28f * d
            canvas.drawRect(ringX - r, ringY - r, ringX + r, ringY + r, ring)
        }
    }

    private fun drawCrosshair(c: Canvas, cx: Float, cy: Float, size: Float) {
        val gap = size * 0.03f
        val len = size * 0.12f
        c.drawLine(cx - gap - len, cy, cx - gap, cy, line)
        c.drawLine(cx + gap, cy, cx + gap + len, cy, line)
        c.drawLine(cx, cy - gap - len, cx, cy - gap, line)
        c.drawLine(cx, cy + gap, cx, cy + gap + len, line)
        c.drawCircle(cx, cy, size * 0.25f, faint)
    }
}

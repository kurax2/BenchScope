package com.benchscope

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View

/** Shows a short-lived square where the user tapped to focus. */
class OverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val d = resources.displayMetrics.density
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
        if (SystemClock.uptimeMillis() < ringUntil) {
            val r = 28f * d
            canvas.drawRect(ringX - r, ringY - r, ringX + r, ringY + r, ring)
        }
    }
}

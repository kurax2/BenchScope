package com.benchscope

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View

/**
 * A virtual lens focus ring: drag sideways to fine-tune focus. Reports movement as a
 * fraction of the view's width, so it works relative to wherever focus currently is.
 */
class FocusRingView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var onStart: (() -> Unit)? = null
    var onDelta: ((Float) -> Unit)? = null
    var onEnd: (() -> Unit)? = null

    private val d = resources.displayMetrics.density
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF2A2A2A.toInt() }
    private val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF9E9E9E.toInt(); strokeWidth = 1.5f * d }
    private val mark = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF00E676.toInt(); strokeWidth = 3f * d }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF757575.toInt(); textSize = 11f * d; textAlign = Paint.Align.CENTER
    }
    private val rect = RectF()
    private var offset = 0f
    private var lastX = 0f
    private var dragging = false

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val h = (44 * d).toInt()
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), resolveSize(h, heightMeasureSpec))
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                lastX = e.x; dragging = true
                onStart?.invoke(); invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = e.x - lastX
                lastX = e.x
                offset += dx
                if (width > 0) onDelta?.invoke(dx / width)
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = false
                parent?.requestDisallowInterceptTouchEvent(false)
                onEnd?.invoke(); invalidate()
                if (e.actionMasked == MotionEvent.ACTION_UP) performClick()
            }
        }
        return true
    }

    override fun performClick(): Boolean { super.performClick(); return true }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        rect.set(0f, 0f, w, h)
        c.drawRoundRect(rect, 8 * d, 8 * d, bg)
        val spacing = 10 * d
        var start = offset % spacing
        if (start < 0) start += spacing
        var i = 0
        var x = start
        val major = Math.floorMod(Math.floor((offset / spacing).toDouble()).toInt(), 5)
        while (x < w) {
            val big = (i - major) % 5 == 0
            val len = if (big) h * 0.45f else h * 0.25f
            c.drawLine(x, (h - len) / 2f, x, (h + len) / 2f, tick)
            x += spacing; i++
        }
        c.drawLine(w / 2f, 4 * d, w / 2f, h - 4 * d, mark)
        if (!dragging) {
            c.drawText("◀ farther      drag      closer ▶", w / 2f, h - 5 * d, label)
        }
    }
}

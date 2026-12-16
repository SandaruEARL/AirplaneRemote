package com.earlixlabs.airplanectl.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import com.earlixlabs.airplanectl.R
import kotlin.math.hypot

/** 3x3 grid. Reports the drawn dots as digits 1-9. */
class PatternView(c: Context, a: AttributeSet? = null) : View(c, a) {
    var onPattern: (String) -> Unit = {}
    private val picked = mutableListOf<Int>()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    private fun x(i: Int) = width * (i % 3 + 0.5f) / 3
    private fun y(i: Int) = height * (i / 3 + 0.5f) / 3

    override fun onMeasure(w: Int, h: Int) {
        val side = minOf(MeasureSpec.getSize(w), (280 * resources.displayMetrics.density).toInt())
        setMeasuredDimension(side, side)
    }

    override fun onDraw(cv: Canvas) {
        paint.color = context.getColor(R.color.accent)
        paint.strokeWidth = width / 60f
        for (i in 1 until picked.size)
            cv.drawLine(x(picked[i - 1]), y(picked[i - 1]), x(picked[i]), y(picked[i]), paint)
        for (i in 0..8) {
            paint.color = context.getColor(if (i in picked) R.color.accent else R.color.muted)
            cv.drawCircle(x(i), y(i), width / if (i in picked) 22f else 34f, paint)
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.action == MotionEvent.ACTION_DOWN) { picked.clear(); parent.requestDisallowInterceptTouchEvent(true) }
        for (i in 0..8) if (i !in picked && hypot(e.x - x(i), e.y - y(i)) < width / 9f) {
            picked.lastOrNull()?.let { last ->      // Android also takes a dot that is passed over
                val r = last / 3 + i / 3; val col = last % 3 + i % 3
                if (r % 2 == 0 && col % 2 == 0 && (r / 2 * 3 + col / 2) !in picked) picked += r / 2 * 3 + col / 2
            }
            picked += i
        }
        if (e.action == MotionEvent.ACTION_UP) onPattern(picked.joinToString("") { "${it + 1}" })
        invalidate()
        return true
    }
}

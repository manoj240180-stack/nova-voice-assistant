package com.example.nova

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View

// Dark background with a faint blue grid and a slow scanning line
class GridBackgroundView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private val dp = resources.displayMetrics.density
    private val gridPaint = Paint().apply {
        color = Color.parseColor("#1400E5FF")
        strokeWidth = 1f
    }
    private val scanPaint = Paint()
    private val vignette = Paint()
    private var lines = FloatArray(0)

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val step = 36 * dp
        val list = ArrayList<Float>()
        var x = 0f
        while (x <= w) {
            list.add(x); list.add(0f); list.add(x); list.add(h.toFloat())
            x += step
        }
        var y = 0f
        while (y <= h) {
            list.add(0f); list.add(y); list.add(w.toFloat()); list.add(y)
            y += step
        }
        lines = list.toFloatArray()

        vignette.shader = LinearGradient(
            0f, 0f, 0f, h.toFloat(),
            intArrayOf(
                Color.parseColor("#EE02060F"), Color.TRANSPARENT,
                Color.TRANSPARENT, Color.parseColor("#EE02060F")
            ),
            floatArrayOf(0f, 0.25f, 0.75f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(Color.parseColor("#02060F"))
        canvas.drawLines(lines, gridPaint)

        val period = 7000L
        val f = (SystemClock.uptimeMillis() % period) / period.toFloat()
        val y = f * height
        scanPaint.shader = LinearGradient(
            0f, y - 60 * dp, 0f, y,
            Color.TRANSPARENT, Color.parseColor("#2200E5FF"),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, y - 60 * dp, width.toFloat(), y, scanPaint)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), vignette)

        postInvalidateDelayed(40)
    }
}